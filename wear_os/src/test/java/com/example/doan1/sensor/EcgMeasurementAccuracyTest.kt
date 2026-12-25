package com.example.doan1.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Kiểm tra độ đúng của phép đo: đếm nhịp, vị trí đỉnh R, cực tính và biên độ sóng.
 * Sóng kiểm thử dựng từ các đỉnh Gauss (P, QRS, T) với vị trí đỉnh R biết trước.
 */
class EcgMeasurementAccuracyTest {

    private val fs = 500.0

    private fun gauss(t: Double, center: Double, sigma: Double, amp: Double): Double {
        val z = (t - center) / sigma
        return if (abs(z) > 6) 0.0 else amp * exp(-0.5 * z * z)
    }

    /** Một nhịp hẹp (xoang) có đỉnh R dương tại [r] giây. */
    private fun sinusBeat(t: Double, r: Double, rMv: Double, tMv: Double): Double =
        gauss(t, r - 0.16, 0.022, 0.10 * rMv) +
            gauss(t, r - 0.026, 0.008, -0.10 * rMv) +
            gauss(t, r, 0.011, rMv) +
            gauss(t, r + 0.028, 0.009, -0.20 * rMv) +
            gauss(t, r + 0.28, 0.038, tMv)

    /** Một nhịp thất giãn rộng, phức bộ chính hướng xuống. */
    private fun negativeVentricularBeat(t: Double, r: Double, mv: Double): Double =
        gauss(t, r, 0.028, -mv) + gauss(t, r + 0.30, 0.055, 0.35 * mv)

    private class Run(
        val processor: EcgSignalProcessor,
        val beats: List<FloatArray>,
        val peaks: List<Int>
    )

    private fun run(durationSeconds: Double, signal: (Double) -> Double): Run {
        val processor = EcgSignalProcessor()
        val beats = mutableListOf<FloatArray>()
        val peaks = mutableListOf<Int>()
        processor.onBeatSegmentedWithIndex = { beat, index ->
            beats.add(beat)
            peaks.add(index)
        }
        processor.startSessionWaveformRecording()
        for (i in 0 until (durationSeconds * fs).toInt()) {
            processor.processSample(signal(i / fs).toFloat())
        }
        return Run(processor, beats, peaks)
    }

    private fun rTimes(durationSeconds: Double, rr: Double, first: Double = 0.5): List<Double> =
        generateSequence(first) { it + rr }.takeWhile { it < durationSeconds - 0.5 }.toList()

    @Test
    fun tallTWaveIsNotCountedAsSecondBeat() {
        val rs = rTimes(30.0, 1.0)
        val result = run(30.0) { t -> rs.sumOf { sinusBeat(t, it, rMv = 1.4, tMv = 0.55) } }

        assertTrue(
            "60 BPM với sóng T cao không được đếm đôi (đo được ${result.processor.getSessionAverageBpm()} BPM, ${result.beats.size} nhịp)",
            result.processor.getSessionAverageBpm() in 58..62 && result.beats.size <= rs.size
        )
    }

    @Test
    fun beatCountDoesNotDependOnSignalAmplitude() {
        val rs = rTimes(30.0, 0.8)
        for (scale in listOf(0.25, 0.5, 1.0, 1.8)) {
            val result = run(30.0) { t -> rs.sumOf { sinusBeat(t, it, rMv = scale, tMv = 0.30 * scale) } }
            assertTrue(
                "R = $scale mV: cần ${rs.size} nhịp (cho phép thiếu 2 nhịp ở hai đầu), đo được ${result.beats.size}",
                result.beats.size in (rs.size - 2)..rs.size
            )
        }
    }

    @Test
    fun reportedPeakIndexPointsAtTheRealRPeak() {
        val rs = rTimes(20.0, 0.85)
        val result = run(20.0) { t -> rs.sumOf { sinusBeat(t, it, rMv = 1.0, tMv = 0.25) } }
        val wave = result.processor.getSessionWaveformDownsampled(step = 1)

        assertTrue("Phải có nhịp để kiểm tra", result.peaks.size >= 15)
        for (peak in result.peaks) {
            val from = (peak - 30).coerceAtLeast(0)
            val to = (peak + 30).coerceAtMost(wave.size - 1)
            val trueMax = (from..to).maxByOrNull { wave[it] } ?: -1
            // Sóng lưu đã lọc hai chiều nên đỉnh có thể lệch 1 mẫu (3 ms) so với lúc dò
            assertTrue("Đỉnh R ở $peak, đỉnh của sóng đã lưu ở $trueMax", abs(trueMax - peak) <= 1)
        }
    }

    @Test
    fun wideBeatIsCenteredOnItsMainDeflection() {
        val rs = rTimes(24.0, 0.9)
        val result = run(24.0) { t ->
            rs.withIndex().sumOf { (i, r) ->
                if (i % 5 == 4) negativeVentricularBeat(t, r, 1.3) else sinusBeat(t, r, 0.9, 0.2)
            }
        }
        val wide = result.beats.filter { beat -> beat.indices.minByOrNull { beat[it] } in 80..100 }
        assertTrue("Phải thấy các nhịp thất hướng xuống, tâm tại index 90 (thấy ${wide.size})", wide.size >= 4)
        for (beat in wide) {
            assertEquals("Đáy của nhịp thất phải nằm đúng index 90", 90, beat.indices.minByOrNull { beat[it] })
        }
    }

    @Test
    fun downwardBeatKeepsItsPolarityLikeTrainingData() {
        val rs = rTimes(24.0, 0.9)
        val result = run(24.0) { t ->
            rs.withIndex().sumOf { (i, r) ->
                if (i % 5 == 4) negativeVentricularBeat(t, r, 1.3) else sinusBeat(t, r, 0.9, 0.2)
            }
        }
        // Dữ liệu huấn luyện không đảo cực, nên nhịp hướng xuống phải vào model với đáy (0.0) tại đỉnh QRS
        val downward = result.beats.count { it[90] < 0.05f }
        assertTrue("Nhịp thất hướng xuống bị lật ngược trước khi đưa vào model (còn $downward nhịp đúng chiều)", downward >= 4)
    }

    @Test
    fun recordedWaveformKeepsTrueAmplitudeInMillivolts() {
        val rs = rTimes(20.0, 0.85)
        fun peakOf(rMv: Double): Float {
            val result = run(20.0) { t -> rs.sumOf { sinusBeat(t, it, rMv = rMv, tMv = 0.2 * rMv) } }
            return result.processor.getSessionWaveformDownsampled(step = 1).drop(720).max()
        }
        val small = peakOf(0.4)
        val large = peakOf(1.6)
        assertTrue("Đỉnh R 0,4 mV phải được lưu bằng mV (đo được $small)", small in 0.25f..0.42f)
        assertEquals("Đỉnh R cao gấp 4 phải được lưu cao gấp 4, không bị cắt", 4.0f, large / small, 0.05f)
    }

    @Test
    fun rrIntervalsStaySteadyWhenRAndSWavesAreNearlyEqual() {
        val rs = rTimes(30.0, 0.8)
        // R và S gần bằng nhau, biên độ dao động nhẹ theo nhịp thở: đỉnh không được nhảy qua lại giữa R và S
        val result = run(30.0) { t ->
            val breathing = 0.06 * sin(2 * PI * 0.25 * t)
            rs.sumOf { gauss(t, it, 0.011, 0.60 + breathing) + gauss(t, it + 0.034, 0.011, -0.60 + breathing) }
        }
        val intervals = result.processor.getSessionRrIntervals()
        assertTrue("Phải có đủ khoảng R-R (có ${intervals.size})", intervals.size >= 30)
        assertTrue("R-R phải đều 800 ms, đo được $intervals", intervals.all { it in 790L..810L })
    }

    @Test
    fun detectionRecoversAfterStrongContactArtifact() {
        val rs = rTimes(30.0, 0.8)
        val result = run(30.0) { t ->
            val artifact = if (t in 4.0..4.6) 2.4 * sin(2 * PI * 9.0 * t) else 0.0
            rs.sumOf { sinusBeat(t, it, rMv = 0.5, tMv = 0.12) } + artifact
        }
        val after = rs.count { it > 8.0 }
        val detectedAfter = result.peaks.count { it > 8.0 * 360 }
        assertTrue("Sau nhiễu chạm tay phải bắt lại đủ nhịp (cần $after, có $detectedAfter)", detectedAfter in (after - 1)..after)
    }

    @Test
    fun shortContactLossDoesNotCreateFalseRrIntervals() {
        val rs = rTimes(30.0, 0.8)
        val processor = EcgSignalProcessor()
        val peaks = mutableListOf<Int>()
        processor.onBeatSegmentedWithIndex = { _, index -> peaks.add(index) }
        processor.startSessionWaveformRecording()
        for (i in 0 until 15000) {
            val t = i / fs
            // Hở ngón tay 0,5 giây giữa phiên; cảm biến vẫn báo mẫu nhưng không có ECG
            if (t in 12.2..12.7) {
                processor.processLeadOffSample()
            } else {
                processor.processSample((0.3 + rs.sumOf { sinusBeat(t, it, 0.8, 0.2) }).toFloat())
            }
        }
        val intervals = processor.getSessionRrIntervals()
        assertTrue("Không được sinh R-R giả quanh chỗ hở: $intervals", intervals.all { it in 790L..810L })
        assertTrue("Các nhịp ngoài chỗ hở vẫn phải được đo (có ${intervals.size} R-R)", intervals.size >= 30)
        for (rr in processor.getSessionRr()) {
            assertTrue("R-R phải nối hai nhịp đã cắt: ${rr.fromPeak} -> ${rr.toPeak}", rr.fromPeak in peaks && rr.toPeak in peaks)
            assertEquals((rr.toPeak - rr.fromPeak) * 1000L / 360, rr.ms)
        }
        val expectedLast = rs.last() * 360
        assertTrue("Vị trí nhịp sau chỗ hở phải đúng thời gian thật (cần ~$expectedLast, có ${peaks.last()})", abs(peaks.last() - expectedLast) < 10)
    }

    @Test
    fun noiseWithoutHeartbeatDoesNotProduceManyBeats() {
        val random = java.util.Random(7)
        val result = run(30.0) { random.nextGaussian() * 0.02 }
        assertEquals("Nhiễu nền 20 µV không có tim đập thì không được sinh nhịp", 0, result.beats.size)
    }

    /** Nhiễu cơ (run tay) dải 10-45 Hz, dựng từ nhiều sóng sin pha ngẫu nhiên, độ lệch chuẩn [rmsMv] */
    private fun muscleNoise(seed: Long, rmsMv: Double): (Double) -> Double {
        val random = java.util.Random(seed)
        val tones = List(60) { Triple(10.0 + 35.0 * random.nextDouble(), 2 * PI * random.nextDouble(), 0.0) }
        val scale = rmsMv / kotlin.math.sqrt(tones.size / 2.0)
        return { t -> scale * tones.sumOf { (f, phase, _) -> sin(2 * PI * f * t + phase) } }
    }

    @Test
    fun muscleNoiseOnASmallQrsDoesNotAddBeats() {
        // Giống các phiên đo thật có QRS chỉ 0,35 mV: nhiễu run tay làm bộ dò cũ đếm thừa tới 20-40 nhịp mỗi 30 giây
        val rs = rTimes(30.0, 0.75)
        for (seed in 1L..3L) {
            val noise = muscleNoise(seed, rmsMv = 0.05)
            val result = run(30.0) { t -> rs.sumOf { sinusBeat(t, it, rMv = 0.35, tMv = 0.10) } + noise(t) }
            val extra = result.peaks.count { p -> rs.none { abs(p - (it * 360).toInt()) < 20 } }
            assertTrue("Nhiễu cơ (lần $seed) sinh $extra nhịp thừa", extra <= 1)
            assertTrue("Lần $seed: ${result.processor.getSessionAverageBpm()} BPM, thật là 80", result.processor.getSessionAverageBpm() in 78..82)
        }
    }
}
