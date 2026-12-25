package com.example.doan1.sensor

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Loại nhiễu đang chiếm phần cuối của sóng, để nhắc người đo đúng cách khắc phục */
enum class SignalProblem { NONE, DRIFT, TREMOR }

/**
 * Kết quả xét một đoạn sóng ngắn. [level] là mức nhiễu so với ngưỡng (lớn hơn trong hai loại run cơ và trôi nền):
 * từ 1 trở lên là quá ngưỡng.
 */
data class SignalCheck(val problem: SignalProblem, val level: Float)

/**
 * Các đoạn 0,1 giây của phiên đo không dùng để phân loại: đường nền trôi (ngón tay chưa tiếp xúc vững)
 * hoặc run cơ (tay căng, không tựa).
 */
class NoiseMap(
    private val isDrifting: BooleanArray,
    private val isTremor: BooleanArray = BooleanArray(isDrifting.size),
    /** Độ trôi nền chia biên độ QRS ở gần, mỗi 0,1 giây */
    private val driftRatio: FloatArray = FloatArray(isDrifting.size),
    /** Độ run cơ chia biên độ QRS trung vị, mỗi 0,1 giây */
    private val tremorRatio: FloatArray = FloatArray(isDrifting.size),
    /** Ngón tay hở khỏi phím (kèm khoảng lắng sau khi chạm lại), mỗi 0,1 giây */
    private val isContactLost: BooleanArray = BooleanArray(isDrifting.size)
) {

    private val isNoisy = BooleanArray(isDrifting.size) { isDrifting[it] || isTremor[it] || isContactLost[it] }

    /** Bản đồ này cộng thêm các đoạn ngón tay xê dịch quanh [peaks], tính là đường nền không yên */
    fun withFingerShiftsAt(peaks: List<Int>): NoiseMap {
        val drifting = isDrifting.copyOf()
        for (peak in peaks) for (k in SignalStability.pointsAroundBeat(peak, drifting.size)) drifting[k] = true
        return NoiseMap(drifting, isTremor, driftRatio, tremorRatio, isContactLost)
    }

    val cleanSeconds: Float get() = isNoisy.count { !it } / SignalStability.POINTS_PER_SECOND.toFloat()
    val totalSeconds: Float get() = isNoisy.size / SignalStability.POINTS_PER_SECOND.toFloat()
    val tremorSeconds: Float get() = isTremor.count { it } / SignalStability.POINTS_PER_SECOND.toFloat()

    /** Chất lượng tín hiệu của phiên = phần trăm thời gian có sóng sạch */
    val cleanPercent: Int get() = if (isNoisy.isEmpty()) 0 else (100 * cleanSeconds / totalSeconds).toInt()

    /** @param position vị trí tính bằng mẫu 360 Hz từ đầu phiên, cùng gốc với SessionBeat.peakSampleIndex */
    fun isNoisyAt(position: Int): Boolean =
        isNoisy.isEmpty() || isNoisy[(position / SignalStability.SAMPLES_PER_POINT).coerceIn(isNoisy.indices)]

    fun isTremorAt(position: Int): Boolean =
        isTremor.isNotEmpty() && isTremor[(position / SignalStability.SAMPLES_PER_POINT).coerceIn(isTremor.indices)]

    /** Nhiễu chiếm quá nửa [seconds] giây gần nhất thì báo loại nhiễu nhiều hơn */
    fun recentProblem(seconds: Int): SignalProblem {
        val from = (isNoisy.size - seconds * SignalStability.POINTS_PER_SECOND).coerceAtLeast(0)
        val count = isNoisy.size - from
        if (count == 0) return SignalProblem.NONE
        val tremor = (from until isNoisy.size).count { isTremor[it] }
        val drift = (from until isNoisy.size).count { isDrifting[it] }
        return when {
            (from until isNoisy.size).count { isNoisy[it] } * 2 <= count -> SignalProblem.NONE
            tremor >= drift -> SignalProblem.TREMOR
            else -> SignalProblem.DRIFT
        }
    }

    /** Mức run cơ trung bình từng giây, cùng đơn vị với [SignalStability.MAX_TREMOR_RATIO] */
    fun tremorPerSecond(): FloatArray = perSecond(tremorRatio)

    /** Độ trôi nền trung bình từng giây, cùng đơn vị với [SignalStability.MAX_DRIFT_RATIO] */
    fun driftPerSecond(): FloatArray = perSecond(driftRatio)

    /** Mức nhiễu trung bình của [seconds] giây gần nhất so với ngưỡng; từ 1 trở lên là quá ngưỡng */
    fun recentLevel(seconds: Int = 1): Float {
        val from = (tremorRatio.size - seconds * SignalStability.POINTS_PER_SECOND).coerceAtLeast(0)
        if (from >= tremorRatio.size) return 0f
        return (from until tremorRatio.size).map {
            max(tremorRatio[it] / SignalStability.MAX_TREMOR_RATIO, driftRatio[it] / SignalStability.MAX_DRIFT_RATIO)
        }.average().toFloat()
    }

    private fun perSecond(values: FloatArray): FloatArray {
        val step = SignalStability.POINTS_PER_SECOND
        return FloatArray((values.size + step - 1) / step) { second ->
            val from = second * step
            val to = min(values.size, from + step)
            (from until to).map { values[it] }.average().toFloat()
        }
    }

    fun isCleanBetween(from: Int, to: Int): Boolean =
        (from / SignalStability.SAMPLES_PER_POINT..to / SignalStability.SAMPLES_PER_POINT)
            .none { isNoisyAt(it * SignalStability.SAMPLES_PER_POINT) }
}

/**
 * Đo độ trôi đường nền do ngón tay chưa tiếp xúc vững. Đường nền là trung vị trượt 600 ms nên QRS, kể cả nhịp thất rộng,
 * gần như không làm nó dịch. Độ trôi quanh mỗi thời điểm được so với biên độ QRS ở gần đó của chính người đo.
 *
 * Ngưỡng chọn trên DS1 có ghép nhiễu điện cực mô phỏng: loại khoảng 85% nhịp bị báo nhầm do nhiễu và chỉ mất khoảng 1% nhịp
 * thất thật, kể cả khi nhịp thất được phóng cao gấp đôi. Đổi ngưỡng thì phải đo lại cả hai con số này.
 */
object SignalStability {
    const val SAMPLES_PER_POINT = 36
    const val POINTS_PER_SECOND = 10
    const val MAX_DRIFT_RATIO = 0.31f
    /**
     * Run cơ: độ lệch chuẩn của phần sóng nhanh hơn ~18 Hz, so với biên độ QRS trung vị, đo trên sóng ĐÃ khử điện lưới
     * (SessionWaveformCleaner). Chọn trên DS1, kiểm định chéo theo bệnh nhân: ghép run tay 10-45 Hz thì phiên bình thường
     * gần như không bị báo nhầm nhịp thất tới mức 0,06, rồi 5% ở 0,06-0,07, 14% ở 0,07-0,08 và 33% ở 0,08-0,09.
     */
    const val MAX_TREMOR_RATIO = 0.055f

    /**
     * Nhiễu trong đoạn nghỉ giữa hai nhịp so với biên độ QRS trung vị. Chọn trên DS1 ghép sóng nhiễu thật của đồng hồ: cùng với
     * SessionWaveformCleaner, so với cách xử lý cũ thì số phiên bình thường bị báo nhầm giảm từ 12% xuống 9%, số phiên có
     * nhịp thất được bắt đúng tăng từ 69% lên 76%; trên DS1 sạch không đổi.
     */
    const val MAX_REST_RATIO = 0.08f
    /** Đoạn nghỉ bắt đầu sau nửa khoảng R-R, sớm nhất 360 ms sau đỉnh R (qua sóng T), và dừng 200 ms trước đỉnh R kế (trước sóng P) */
    private const val MIN_REST_START = 130
    private const val P_WAVE_SAMPLES = 72
    private const val MIN_REST_SAMPLES = 18
    private const val MAX_REST_INTERVAL = 720
    /** Nhịp bị loại thì 0,4 giây mỗi bên không tính là sóng sạch */
    private const val RESTLESS_HALF_WIDTH = 144

    /** Số mẫu 360 Hz gần nhất cần cho [isCalm]: 2 giây để xét, cộng 0,6 giây để trung vị ở đầu đoạn đủ dữ liệu */
    const val CALM_WINDOW_SAMPLES = 936

    private const val DECIMATION = 6
    private const val MEDIAN_HALF_WIDTH = 18
    /** Xét độ trôi trong khoảng 1,5 giây mỗi bên */
    private const val DRIFT_HALF_WIDTH = 15
    private const val CALM_POINTS = 20
    /** Nhịp cách chừng này mẫu (2 giây) được coi là ở gần: phủ hết khoảng xét độ trôi và sóng T của nhịp ngay trước đó */
    private const val NEARBY_BEAT_SAMPLES = 720
    private const val QRS_HALF_WIDTH = 36
    /** Phần sóng nhanh = sóng trừ trung bình 25 ms quanh nó */
    private const val TREMOR_SMOOTHING_HALF = 4
    /** Đo run cơ trong ±1 giây; lấy trung vị nên QRS, vốn chiếm dưới 20% thời gian, không làm tăng số đo */
    private const val TREMOR_HALF_WIDTH = 360
    /** Độ lệch chuẩn = 1,4826 x trung vị độ lệch tuyệt đối khi nhiễu phân bố chuẩn */
    private const val MAD_TO_SIGMA = 1.4826f
    private const val MAX_REPORTED_RATIO = 10f
    /** Sau khi chạm lại, bộ lọc và điện cực cần khoảng 0,5 giây để lắng: vẫn tính là nhiễu */
    private const val LEAD_OFF_SETTLE_POINTS = 5

    /**
     * @param waveform sóng đã khử điện lưới (SessionWaveformCleaner.denoise) nhưng CHƯA bù nền, để còn đo được độ trôi
     * @param leadOff true ở mẫu ghi lúc ngón tay hở khỏi phím (cùng độ dài [waveform]); null nếu không có thông tin
     */
    fun noiseMap(waveform: FloatArray, peaks: List<Int>, leadOff: BooleanArray? = null): NoiseMap {
        val baseline = baselineOf(waveform)
        val beats = peaks.filter { it in waveform.indices }
            .map { it to span(waveform, baseline, it - QRS_HALF_WIDTH, it + QRS_HALF_WIDTH) }
        val typicalAmplitude = if (beats.isEmpty()) 0f else beats.map { it.second }.sorted()[beats.size / 2]
        val fastPart = fastPartOf(waveform)
        val tremorLevels = FloatArray(baseline.size) { k -> tremorLevel(fastPart, k * SAMPLES_PER_POINT) }
        val tremor = BooleanArray(baseline.size) { k -> tremorLevels[k] > MAX_TREMOR_RATIO * typicalAmplitude }
        val driftLevels = FloatArray(baseline.size)
        val driftAmplitudes = FloatArray(baseline.size)
        val drift = BooleanArray(baseline.size) { k ->
            // Nhịp thất thường cao hơn hẳn nhịp thường và sóng T của nó cũng lớn theo, nên phải so với chính nhịp ở gần đó.
            // Chỉ so với biên độ trung vị thì người có nhịp thất lớn bị coi nhầm là nhiễu.
            val amplitude = beats.filter { abs(it.first - k * SAMPLES_PER_POINT) <= NEARBY_BEAT_SAMPLES }
                .fold(typicalAmplitude) { largest, beat -> max(largest, beat.second) }
            driftLevels[k] = driftBetween(baseline, k - DRIFT_HALF_WIDTH, k + DRIFT_HALF_WIDTH)
            driftAmplitudes[k] = amplitude
            driftLevels[k] > MAX_DRIFT_RATIO * amplitude
        }
        for (peak in restlessBeats(waveform, baseline, beats.map { it.first }.sorted(), typicalAmplitude)) {
            for (k in pointsAroundBeat(peak, drift.size)) {
                // Có kèm nhiều sóng nhanh thì là tay đang run, còn lại là ngón tay cử động: mỗi loại một cách nhắc
                if (tremorLevels[k] > MAX_TREMOR_RATIO / 2 * typicalAmplitude) tremor[k] = true else drift[k] = true
            }
        }
        return NoiseMap(
            drift, tremor,
            driftRatio = FloatArray(baseline.size) { ratio(driftLevels[it], driftAmplitudes[it]) },
            tremorRatio = FloatArray(baseline.size) { ratio(tremorLevels[it], typicalAmplitude) },
            isContactLost = contactLostPoints(leadOff, baseline.size)
        )
    }

    /** Các điểm 0,1 giây bị loại cùng với nhịp ở [peak] */
    internal fun pointsAroundBeat(peak: Int, pointCount: Int): IntRange =
        max(0, (peak - RESTLESS_HALF_WIDTH) / SAMPLES_PER_POINT)..min(pointCount - 1, (peak + RESTLESS_HALF_WIDTH) / SAMPLES_PER_POINT)

    /**
     * Đỉnh R của các nhịp có đoạn nghỉ giữa hai nhịp (sau sóng T, trước sóng P) không phẳng: ngón tay cử động nhẹ sinh nhiễu
     * vài Hz, quá chậm để là run cơ và quá nhanh để là trôi nền. Mức của mỗi nhịp là trung vị 5 nhịp quanh nó, nên một nhịp
     * thất lẻ có sóng T dài không bị loại.
     */
    private fun restlessBeats(waveform: FloatArray, baseline: FloatArray, peaks: List<Int>, typicalAmplitude: Float): List<Int> {
        if (typicalAmplitude <= 0f) return emptyList()
        val levels = List(peaks.size) { i ->
            if (i == 0) null else restLevel(waveform, baseline, peaks[i - 1], peaks[i])?.let { it / typicalAmplitude }
        }
        return peaks.filterIndexed { i, _ ->
            val around = levels.subList(max(0, i - 2), min(levels.size, i + 3)).filterNotNull().sorted()
            around.isNotEmpty() && (around[(around.size - 1) / 2] + around[around.size / 2]) / 2 > MAX_REST_RATIO
        }
    }

    /** Độ lệch chuẩn của đoạn nghỉ giữa hai nhịp quanh đường thẳng khớp nhất; null khi đoạn quá ngắn (nhịp nhanh) hoặc sót nhịp */
    private fun restLevel(waveform: FloatArray, baseline: FloatArray, previous: Int, next: Int): Float? {
        val interval = next - previous
        val from = previous + max(interval / 2, MIN_REST_START)
        val count = next - P_WAVE_SAMPLES - from
        if (interval > MAX_REST_INTERVAL || count < MIN_REST_SAMPLES) return null
        return deviationFromLine(DoubleArray(count) { (waveform[from + it] - baselineAt(baseline, from + it)).toDouble() })
    }

    /** Độ lệch chuẩn quanh đường thẳng khớp nhất với [values] */
    internal fun deviationFromLine(values: DoubleArray): Float {
        val middle = (values.size - 1) / 2.0
        val mean = values.average()
        var slope = 0.0
        var spread = 0.0
        for (i in values.indices) {
            slope += (i - middle) * (values[i] - mean)
            spread += (i - middle) * (i - middle)
        }
        slope /= spread
        return kotlin.math.sqrt(values.indices.sumOf { i -> (values[i] - mean - slope * (i - middle)).let { it * it } } / values.size).toFloat()
    }

    private fun contactLostPoints(leadOff: BooleanArray?, points: Int): BooleanArray {
        val lost = BooleanArray(points)
        if (leadOff == null) return lost
        var settleLeft = 0
        for (k in 0 until points) {
            val from = k * SAMPLES_PER_POINT
            val to = min(leadOff.size, from + SAMPLES_PER_POINT)
            val off = (from until to).any { leadOff[it] }
            if (off) settleLeft = LEAD_OFF_SETTLE_POINTS + 1
            if (settleLeft > 0) {
                lost[k] = true
                settleLeft--
            }
        }
        return lost
    }

    /** Chưa có nhịp nào để so thì coi như nhiễu rất lớn; chặn trên để còn ghi được vào JSON */
    private fun ratio(level: Float, amplitude: Float): Float = when {
        amplitude > 0f -> min(level / amplitude, MAX_REPORTED_RATIO)
        level > 0f -> MAX_REPORTED_RATIO
        else -> 0f
    }

    /**
     * Xét 2 giây sóng gần nhất lúc chờ ổn định, cùng cách đo với bản đồ nhiễu cuối phiên: run cơ so với biên độ QRS trung vị
     * của các nhịp vừa dò được trong đoạn. Trôi nền so với biên độ đỉnh-đáy như [isCalm].
     *
     * Chưa dò được nhịp nào (bộ dò còn đang học) thì chỉ có biên độ đỉnh-đáy của cả đoạn, lớn hơn QRS khi có gai nhiễu, nên
     * run tay trông nhỏ đi: lúc đó chỉ báo được là có nhiễu, không báo được là sóng sạch (trả về null để chờ thêm).
     *
     * @param peaks vị trí đỉnh R trong [recentWaveform]
     */
    fun settlingCheck(recentWaveform: FloatArray, peaks: List<Int> = emptyList()): SignalCheck? {
        if (recentWaveform.size < CALM_WINDOW_SAMPLES) return null
        val baseline = baselineOf(recentWaveform)
        val last = baseline.size - 1
        val first = last - CALM_POINTS
        val firstSample = first * SAMPLES_PER_POINT
        val windowSpan = span(recentWaveform, baseline, firstSample, recentWaveform.size - 1)
        val qrsSpans = peaks.filter { it in recentWaveform.indices }
            .map { span(recentWaveform, baseline, it - QRS_HALF_WIDTH, it + QRS_HALF_WIDTH) }.sorted()
        val amplitude = if (qrsSpans.isEmpty()) windowSpan else qrsSpans[qrsSpans.size / 2]
        val driftLevel = ratio(driftBetween(baseline, first, last), windowSpan) / MAX_DRIFT_RATIO
        val fastPart = fastPartOf(recentWaveform.copyOfRange(firstSample, recentWaveform.size))
        fastPart.sort()
        val tremorLevel = ratio(MAD_TO_SIGMA * fastPart[fastPart.size / 2], amplitude) / MAX_TREMOR_RATIO
        val problem = when {
            driftLevel > 1f -> SignalProblem.DRIFT
            tremorLevel > 1f -> SignalProblem.TREMOR
            qrsSpans.isEmpty() -> return null
            else -> SignalProblem.NONE
        }
        return SignalCheck(problem, max(driftLevel, tremorLevel))
    }

    /** |sóng - trung bình 9 mẫu quanh nó|, chỉ ở mẫu chẵn (đủ cho trung vị, nhẹ gấp đôi) */
    private fun fastPartOf(waveform: FloatArray): FloatArray = FloatArray((waveform.size + 1) / 2) { j ->
        val i = 2 * j
        var sum = 0f
        for (q in -TREMOR_SMOOTHING_HALF..TREMOR_SMOOTHING_HALF) sum += waveform[(i + q).coerceIn(waveform.indices)]
        abs(waveform[i] - sum / (2 * TREMOR_SMOOTHING_HALF + 1))
    }

    private fun tremorLevel(fastPart: FloatArray, center: Int): Float {
        val from = max(0, (center - TREMOR_HALF_WIDTH) / 2)
        val to = min(fastPart.size - 1, (center + TREMOR_HALF_WIDTH) / 2)
        if (to < from) return 0f
        val window = fastPart.copyOfRange(from, to + 1)
        window.sort()
        return MAD_TO_SIGMA * window[window.size / 2]
    }

    /** Đường nền 2 giây gần nhất đã yên chưa; dùng khi chưa biết vị trí đỉnh R nào. */
    fun isCalm(recentWaveform: FloatArray): Boolean {
        if (recentWaveform.size < CALM_WINDOW_SAMPLES) return false
        val baseline = baselineOf(recentWaveform)
        val last = baseline.size - 1
        val first = last - CALM_POINTS
        val amplitude = span(recentWaveform, baseline, first * SAMPLES_PER_POINT, recentWaveform.size - 1)
        return driftBetween(baseline, first, last) <= MAX_DRIFT_RATIO * amplitude
    }

    /**
     * Trung vị trượt 600 ms, mỗi 0,1 giây một điểm. Ở hai đầu dùng lại cửa sổ đủ 600 ms gần nhất: cửa sổ bị cắt ngắn
     * sẽ lệch theo nhịp rơi đúng mép và bị hiểu nhầm là trôi nền.
     */
    internal fun baselineOf(waveform: FloatArray): FloatArray {
        val coarse = FloatArray((waveform.size + DECIMATION - 1) / DECIMATION) { waveform[it * DECIMATION] }
        val step = SAMPLES_PER_POINT / DECIMATION
        return FloatArray((coarse.size + step - 1) / step) { k ->
            val center = min(k * step, coarse.size - 1 - MEDIAN_HALF_WIDTH).coerceAtLeast(MEDIAN_HALF_WIDTH)
            val window = coarse.copyOfRange(center - MEDIAN_HALF_WIDTH, min(coarse.size, center + MEDIAN_HALF_WIDTH + 1))
            window.sort()
            window[window.size / 2]
        }
    }

    /** Đường nền tại mẫu [i], nội suy giữa hai điểm cách nhau 0,1 giây */
    internal fun baselineAt(baseline: FloatArray, i: Int): Float {
        val left = i / SAMPLES_PER_POINT
        val right = min(left + 1, baseline.size - 1)
        val fraction = (i % SAMPLES_PER_POINT) / SAMPLES_PER_POINT.toFloat()
        return baseline[left] + fraction * (baseline[right] - baseline[left])
    }

    private fun driftBetween(baseline: FloatArray, from: Int, to: Int): Float {
        var lowest = Float.MAX_VALUE
        var highest = -Float.MAX_VALUE
        for (k in max(0, from)..min(baseline.size - 1, to)) {
            lowest = min(lowest, baseline[k])
            highest = max(highest, baseline[k])
        }
        return highest - lowest
    }

    /** Biên độ đỉnh-đáy sau khi trừ đường nền, để nhiễu trôi không làm QRS trông lớn hơn thật. */
    private fun span(waveform: FloatArray, baseline: FloatArray, from: Int, to: Int): Float {
        var lowest = Float.MAX_VALUE
        var highest = -Float.MAX_VALUE
        for (i in max(0, from)..min(waveform.size - 1, to)) {
            val value = waveform[i] - baselineAt(baseline, i)
            lowest = min(lowest, value)
            highest = max(highest, value)
        }
        return highest - lowest
    }
}
