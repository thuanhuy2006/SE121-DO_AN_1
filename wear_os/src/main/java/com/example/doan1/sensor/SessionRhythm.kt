package com.example.doan1.sensor

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Dò lại đỉnh R trên sóng cả phiên đã làm sạch (SessionWaveformCleaner). Dùng cho kết luận cuối phiên: nhịp thất
 * và rung nhĩ.
 *
 * Bộ dò lúc đo phải quyết định ngay từng nhịp nên khi sóng nhiễu nó đếm cả gai nhiễu và đặt đỉnh lệch, làm nhịp đều trông như
 * rung nhĩ, còn nhịp thật ngay sau gai trông như nhịp thất đến sớm. Ở đây đã có cả phiên nên so được mỗi nhịp với các nhịp quanh
 * nó và căn đỉnh theo nhịp mẫu của chính người đo.
 *
 * Chọn trên phần huấn luyện (DS1, thêm 16 bản ghi afdb cho rung nhĩ) ghép nhiễu thật của đồng hồ, chấm ngoài fold theo bệnh nhân:
 * - Nhịp thất: phiên bình thường bị báo nhầm 85% -> 23%, phiên có nhịp thất bắt đúng 97% -> 82%; sóng sạch 3,1% -> 1,4% và 91% -> 90%.
 * - Rung nhĩ: báo nhầm 28% -> 3%, bắt đúng 65% -> 76%; trên sóng sạch 1,5% -> 2,0% và 89% -> 94%.
 */
object SessionRhythm {
    // Butterworth thông dải 6-20 Hz (dải của QRS), bậc 2, Fs = 360 Hz; test_filter.py kiểm tra với SciPy
    private val BAND_B = arrayOf(
        doubleArrayOf(0.012682593853871655, 0.02536518770774331, 0.012682593853871655),
        doubleArrayOf(1.0, -2.0, 1.0)
    )
    private val BAND_A = arrayOf(
        doubleArrayOf(-1.6957730079872027, 0.7797275260623494),
        doubleArrayOf(-1.894373035961656, 0.9078141677508189)
    )

    /** Năng lượng QRS lấy trung bình trong 100 ms */
    private const val ENERGY_WINDOW = 36
    /** Hai nhịp cách nhau ít nhất 300 ms */
    private const val MIN_PEAK_DISTANCE = 108
    /** Nhịp phải mạnh ít nhất bằng chừng này lần mức QRS ở quanh nó. 0,5 thì đếm cả gai nhiễu, 0,7 thì sót nhịp của rung nhĩ */
    private const val STRONG_ENERGY_RATIO = 0.6
    /**
     * Nhịp thất rộng có ít năng lượng ở dải 6-20 Hz nên khi tìm cả chúng thì nới ngưỡng xuống mức này nếu sóng yên. Nền càng nhiễu
     * thì ngưỡng càng về lại [STRONG_ENERGY_RATIO], vì ở đó gai nhiễu cũng đạt 0,4.
     */
    private const val CALM_ENERGY_RATIO = 0.4
    /** Mức nền (trung vị năng lượng chia mức QRS quanh nhịp) coi là yên và coi là nhiễu; ở giữa thì ngưỡng tăng dần */
    private const val CALM_BACKGROUND = 0.09
    private const val NOISY_BACKGROUND = 0.14
    /** Dưới mức này thì không bao giờ là nhịp, kể cả khi biên độ cao: loại sóng T và đường nền trôi */
    private const val MIN_ENERGY_RATIO = 0.25
    /** Nhịp cao ít nhất bằng nhịp thường quanh nó thì giữ dù ít năng lượng: nhịp thất rộng nhưng cao */
    private const val TALL_BEAT_RATIO = 1.0
    private const val AMPLITUDE_RADIUS = 36
    /** Mức QRS = trung vị các đỉnh năng lượng lớn nhất trong từng 1,5 giây, ở ±6 giây quanh nhịp */
    private const val LEVEL_BLOCK = 540
    private const val LEVEL_STEP = 180
    private const val LEVEL_RADIUS = 2160
    private const val PEAK_SEARCH_RADIUS = 27
    private const val INVERTED_RATIO = 1.5f
    /** Căn đỉnh: chỗ giống nhịp mẫu nhất trong ±10 mẫu, so trên đoạn ±100 ms quanh đỉnh */
    private const val ALIGN_RADIUS = 10
    private const val TEMPLATE_HALF_WIDTH = 36
    private const val MIN_TEMPLATE_BEATS = 5

    /**
     * @param waveform sóng cả phiên đã khử nhiễu và bù nền, 360 Hz
     * @param includeWideBeats tìm cả nhịp thất rộng, dùng khi phân loại nhịp
     * @param isNoisyAt đoạn nhiễu: vẫn dò nhịp ở đó nhưng không dùng để dựng nhịp mẫu
     * @return vị trí đỉnh R theo thứ tự thời gian
     */
    fun findPeaks(waveform: FloatArray, includeWideBeats: Boolean = false, isNoisyAt: (Int) -> Boolean): List<Int> {
        if (waveform.size < LEVEL_BLOCK) return emptyList()
        val energy = qrsEnergy(waveform)
        val beats = findBeats(waveform, energy, includeWideBeats)
        if (beats.size < MIN_TEMPLATE_BEATS) return emptyList()

        fun around(center: Int) = max(0, center - PEAK_SEARCH_RADIUS)..min(waveform.size - 1, center + PEAK_SEARCH_RADIUS)
        val up = median(beats.map { center -> around(center).maxOf { waveform[it] }.toDouble() })
        val down = median(beats.map { center -> around(center).maxOf { -waveform[it] }.toDouble() })
        val isInverted = down > INVERTED_RATIO * up
        val peaks = beats.map { center -> if (isInverted) around(center).minBy { waveform[it] } else around(center).maxBy { waveform[it] } }
        return alignToTemplate(waveform, peaks.distinct().sorted(), isNoisyAt)
    }

    private class Candidate(val center: Int, val energyRatio: Double, val height: Double, val level: Double)

    private fun findBeats(waveform: FloatArray, energy: DoubleArray, includeWideBeats: Boolean): List<Int> {
        val blocks = (0..energy.size - LEVEL_BLOCK step LEVEL_STEP).map { from ->
            from + LEVEL_BLOCK / 2 to (from until from + LEVEL_BLOCK).maxOf { energy[it] }
        }
        val candidates = separatedMaxima(energy).mapNotNull { center ->
            val nearby = blocks.filter { abs(it.first - center) <= LEVEL_RADIUS }.map { it.second }
            val level = if (nearby.isEmpty()) 0.0 else median(nearby)
            if (level <= 0 || energy[center] < MIN_ENERGY_RATIO * level) return@mapNotNull null
            val span = max(0, center - AMPLITUDE_RADIUS)..min(waveform.size - 1, center + AMPLITUDE_RADIUS)
            Candidate(center, energy[center] / level, (span.maxOf { waveform[it] } - span.minOf { waveform[it] }).toDouble(), level)
        }
        val strong = candidates.filter { it.energyRatio >= STRONG_ENERGY_RATIO }
        if (!includeWideBeats || strong.size < MIN_TEMPLATE_BEATS) return strong.map { it.center }
        return candidates.filter { candidate ->
            val neighbours = strong.filter { abs(it.center - candidate.center) <= LEVEL_RADIUS }.ifEmpty { strong }
            candidate.energyRatio >= requiredEnergyRatio(energy, candidate) ||
                candidate.height >= TALL_BEAT_RATIO * median(neighbours.map { it.height })
        }.map { it.center }
    }

    private fun requiredEnergyRatio(energy: DoubleArray, candidate: Candidate): Double {
        val around = max(0, candidate.center - LEVEL_RADIUS)..min(energy.size - 1, candidate.center + LEVEL_RADIUS) step 4
        val background = median(around.map { energy[it] }) / candidate.level
        val noisiness = ((background - CALM_BACKGROUND) / (NOISY_BACKGROUND - CALM_BACKGROUND)).coerceIn(0.0, 1.0)
        return CALM_ENERGY_RATIO + noisiness * (STRONG_ENERGY_RATIO - CALM_ENERGY_RATIO)
    }

    /** Các đỉnh của năng lượng cách nhau ít nhất [MIN_PEAK_DISTANCE]; hai đỉnh gần nhau thì giữ đỉnh cao hơn */
    private fun separatedMaxima(energy: DoubleArray): List<Int> {
        val maxima = (1 until energy.size - 1).filter { energy[it] > energy[it - 1] && energy[it] >= energy[it + 1] }
        val dropped = BooleanArray(maxima.size)
        for (i in maxima.indices.sortedByDescending { energy[maxima[it]] }) {
            if (dropped[i]) continue
            var left = i - 1
            while (left >= 0 && maxima[i] - maxima[left] < MIN_PEAK_DISTANCE) dropped[left--] = true
            var right = i + 1
            while (right < maxima.size && maxima[right] - maxima[i] < MIN_PEAK_DISTANCE) dropped[right++] = true
        }
        return maxima.filterIndexed { i, _ -> !dropped[i] }
    }

    private fun alignToTemplate(waveform: FloatArray, peaks: List<Int>, isNoisyAt: (Int) -> Boolean): List<Int> {
        val margin = TEMPLATE_HALF_WIDTH + ALIGN_RADIUS
        val inside = peaks.filter { it >= margin && it < waveform.size - margin }
        if (inside.size < MIN_TEMPLATE_BEATS) return inside
        val calm = inside.filterNot(isNoisyAt)
        val examples = (if (calm.size >= MIN_TEMPLATE_BEATS) calm else inside).map { centered(waveform, it) }
        val template = DoubleArray(2 * TEMPLATE_HALF_WIDTH + 1) { i -> median(examples.map { it[i] }) }
        val mean = template.average()
        for (i in template.indices) template[i] -= mean

        return inside.map { peak ->
            // Bằng điểm thì giữ chỗ gần đỉnh cũ nhất
            (-ALIGN_RADIUS..ALIGN_RADIUS).sortedBy { abs(it) }.maxBy { similarity(centered(waveform, peak + it), template) } + peak
        }.distinct().sorted()
    }

    private fun centered(waveform: FloatArray, center: Int): DoubleArray {
        val segment = DoubleArray(2 * TEMPLATE_HALF_WIDTH + 1) { waveform[center - TEMPLATE_HALF_WIDTH + it].toDouble() }
        val mean = segment.average()
        for (i in segment.indices) segment[i] -= mean
        return segment
    }

    private fun similarity(segment: DoubleArray, template: DoubleArray): Double {
        var product = 0.0
        var power = 0.0
        for (i in segment.indices) {
            product += segment[i] * template[i]
            power += segment[i] * segment[i]
        }
        return if (power > 0) product / sqrt(power) else 0.0
    }

    /** Biên độ hiệu dụng trong [ENERGY_WINDOW] mẫu của phần sóng 6-20 Hz, lọc xuôi rồi ngược nên không lệch pha */
    private fun qrsEnergy(waveform: FloatArray): DoubleArray {
        val x = DoubleArray(waveform.size) { waveform[it].toDouble() }
        repeat(2) {
            for (section in BAND_B.indices) bandpassSection(x, BAND_B[section], BAND_A[section])
            x.reverse()
        }
        val total = DoubleArray(x.size + 1)
        for (i in x.indices) total[i + 1] = total[i] + x[i] * x[i]
        return DoubleArray(x.size) { i ->
            val from = max(0, i - ENERGY_WINDOW / 2)
            val to = min(x.size, i + ENERGY_WINDOW / 2)
            sqrt(max(0.0, total[to] - total[from]) / ENERGY_WINDOW)
        }
    }

    private fun bandpassSection(x: DoubleArray, b: DoubleArray, a: DoubleArray) {
        var z1 = 0.0
        var z2 = 0.0
        for (i in x.indices) {
            val input = x[i]
            val output = b[0] * input + z1
            z1 = b[1] * input - a[0] * output + z2
            z2 = b[2] * input - a[1] * output
            x[i] = output
        }
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }
}
