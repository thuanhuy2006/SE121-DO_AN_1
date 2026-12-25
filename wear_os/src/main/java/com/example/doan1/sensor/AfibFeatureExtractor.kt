package com.example.doan1.sensor

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Một khoảng R-R và vị trí hai đỉnh R ở hai đầu (mẫu 360 Hz từ đầu phiên, cùng gốc với SessionBeat.peakSampleIndex) */
class RrInterval(val fromPeak: Int, val toPeak: Int, val ms: Long)

/**
 * Trích xuất 12 đặc trưng nhịp điệu R-R phục vụ phân loại Rung nhĩ (AFib) ở mức phiên 30s.
 * ĐẢM BẢO PARITY 100% với ai_pipeline/afib_features.py:
 *
 * 0: mean_rr (ms)
 * 1: sdnn (ms, ddof=0)
 * 2: rmssd (ms)
 * 3: cv_rr = sdnn / mean_rr
 * 4: nrmssd = rmssd / mean_rr
 * 5: pnn50 = tỷ lệ |ΔRR| > 50 ms
 * 6: sd1 = sqrt(0.5 * var(diff))
 * 7: sd2 = sqrt(max(2 * sdnn^2 - sd1^2, 0))
 * 8: sd1_sd2 = sd1 / sd2
 * 9: sample_entropy (m=2, r=0.2 * sdnn, max=3.0)
 * 10: tpr (Turning Point Ratio)
 * 11: shannon_entropy (16 bins, chia ln(16))
 */
object AfibFeatureExtractor {
    const val RR_MIN_MS = 330L
    const val RR_MAX_MS = 2000L
    const val MIN_RR_COUNT = 15
    const val NUM_FEATURES = 12
    /** 50 ms: đỉnh dò lúc đo và đỉnh dò lại cách nhau chừng này vẫn là một nhịp */
    private const val MAX_PEAK_OFFSET = 18

    private const val SAMPEN_M = 2
    private const val SAMPEN_R_FACTOR = 0.2
    private const val SAMPEN_MAX = 3.0
    private const val HIST_BINS = 16

    fun filterRrIntervals(rawIntervals: List<Long>): DoubleArray {
        val filtered = ArrayList<Double>(rawIntervals.size)
        for (v in rawIntervals) {
            if (v in RR_MIN_MS..RR_MAX_MS) {
                filtered.add(v.toDouble())
            }
        }
        return filtered.toDoubleArray()
    }

    /**
     * Nhịp đến sớm và khoảng nghỉ bù ngay sau nó tự làm R-R dao động dù nhịp nền đều, nên chỉ xét rung nhĩ trên các khoảng
     * không kề nhịp S, V, F. Nếu bỏ như vậy còn quá ít khoảng thì chỉ bỏ nhịp V và F: khi rung nhĩ thật, nhịp nào đến sớm
     * cũng dễ bị gán nhầm là S. Luật này được chọn trên DS1.
     *
     * @param classByPeak lớp AAMI của từng nhịp theo vị trí đỉnh R dò lúc đo, có thể lệch tới [MAX_PEAK_OFFSET] mẫu so với đỉnh
     * trong [intervals]; nhịp không có nhãn được coi là nhịp nền
     * @return null nếu không còn đủ [MIN_RR_COUNT] khoảng để xét
     */
    fun extractFeaturesWithoutEctopy(intervals: List<RrInterval>, classByPeak: Map<Int, Int>): FloatArray? {
        fun classNear(peak: Int): Int? =
            classByPeak.keys.minByOrNull { abs(it - peak) }?.takeIf { abs(it - peak) <= MAX_PEAK_OFFSET }?.let(classByPeak::get)
        val labelled = intervals.map { Triple(classNear(it.fromPeak), classNear(it.toPeak), it.ms) }
        fun without(vararg excluded: Int) = extractFeatures(
            labelled.filter { (from, to, _) -> from !in excluded.toList() && to !in excluded.toList() }.map { it.third }
        )
        return without(1, 2, 3) ?: without(2, 3)
    }

    fun extractFeatures(rrMsList: List<Long>): FloatArray? {
        val rr = filterRrIntervals(rrMsList)
        val n = rr.size
        if (n < MIN_RR_COUNT) return null

        var sum = 0.0
        for (v in rr) sum += v
        val meanRr = sum / n

        var sumSqDev = 0.0
        for (v in rr) {
            val d = v - meanRr
            sumSqDev += d * d
        }
        val sdnn = sqrt(sumSqDev / n)

        val diffCount = n - 1
        val diff = DoubleArray(diffCount)
        var sumDiffSq = 0.0
        var diffSum = 0.0
        var pnn50Count = 0

        for (i in 0 until diffCount) {
            val d = rr[i + 1] - rr[i]
            diff[i] = d
            sumDiffSq += d * d
            diffSum += d
            if (abs(d) > 50.0) {
                pnn50Count++
            }
        }

        val rmssd = sqrt(sumDiffSq / diffCount)
        val cvRr = if (meanRr > 1e-6) sdnn / meanRr else 0.0
        val nrmssd = if (meanRr > 1e-6) rmssd / meanRr else 0.0
        val pnn50 = pnn50Count.toDouble() / diffCount

        val diffMean = diffSum / diffCount
        var varDiffSum = 0.0
        for (d in diff) {
            val dev = d - diffMean
            varDiffSum += dev * dev
        }
        val varDiff = varDiffSum / diffCount
        val sd1 = sqrt(0.5 * varDiff)
        val sd2 = sqrt(max(2.0 * sdnn * sdnn - sd1 * sd1, 0.0))
        val sd1Sd2 = if (sd2 > 1e-6) sd1 / sd2 else 0.0

        val sampen = computeSampleEntropy(rr, SAMPEN_M, SAMPEN_R_FACTOR * sdnn)

        var turning = 0
        for (i in 1 until n - 1) {
            val prev = rr[i - 1]
            val curr = rr[i]
            val next = rr[i + 1]
            if ((curr > prev && curr > next) || (curr < prev && curr < next)) {
                turning++
            }
        }
        val tpr = turning.toDouble() / (n - 2)

        var rrMin = Double.MAX_VALUE
        var rrMax = Double.MIN_VALUE
        for (v in rr) {
            if (v < rrMin) rrMin = v
            if (v > rrMax) rrMax = v
        }

        val shannon = if (rrMax - rrMin < 1e-6) {
            0.0
        } else {
            val binWidth = (rrMax - rrMin) / HIST_BINS
            val counts = IntArray(HIST_BINS)
            for (v in rr) {
                var binIdx = ((v - rrMin) / binWidth).toInt()
                if (binIdx >= HIST_BINS) binIdx = HIST_BINS - 1
                if (binIdx < 0) binIdx = 0
                counts[binIdx]++
            }
            var h = 0.0
            for (c in counts) {
                if (c > 0) {
                    val p = c.toDouble() / n
                    h -= p * ln(p)
                }
            }
            h / ln(HIST_BINS.toDouble())
        }

        return floatArrayOf(
            meanRr.toFloat(),
            sdnn.toFloat(),
            rmssd.toFloat(),
            cvRr.toFloat(),
            nrmssd.toFloat(),
            pnn50.toFloat(),
            sd1.toFloat(),
            sd2.toFloat(),
            sd1Sd2.toFloat(),
            sampen.toFloat(),
            tpr.toFloat(),
            shannon.toFloat()
        )
    }

    private fun computeSampleEntropy(x: DoubleArray, m: Int, r: Double): Double {
        val n = x.size
        if (n <= m + 1 || r <= 0.0) return 0.0

        var b = 0
        var a = 0

        for (i in 0 until (n - m)) {
            for (j in (i + 1) until (n - m)) {
                var match = true
                for (k in 0 until m) {
                    if (abs(x[i + k] - x[j + k]) > r) {
                        match = false
                        break
                    }
                }
                if (match) {
                    b++
                    if (abs(x[i + m] - x[j + m]) <= r) {
                        a++
                    }
                }
            }
        }

        if (b == 0) return 0.0
        if (a == 0) return SAMPEN_MAX
        val valEn = -ln(a.toDouble() / b.toDouble())
        return min(valEn, SAMPEN_MAX)
    }
}
