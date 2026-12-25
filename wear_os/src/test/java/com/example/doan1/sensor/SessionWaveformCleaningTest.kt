package com.example.doan1.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Nhiễu điện lưới và trôi nền chậm phải được làm sạch thay vì làm hỏng cả phiên.
 * Mức nhiễu lấy theo các phiên đo thật từ 12/12: 50 Hz cao 0,4-0,9 mV ở tần số 50,1-50,25 Hz, QRS khoảng 0,5 mV.
 */
class SessionWaveformCleaningTest {

    private val fs = 500.0
    private val rs = generateSequence(0.5) { it + 0.8 }.takeWhile { it < 39.5 }.toList()

    private fun gauss(t: Double, center: Double, sigma: Double, amp: Double): Double {
        val z = (t - center) / sigma
        return if (abs(z) > 6) 0.0 else amp * exp(-0.5 * z * z)
    }

    private fun sinusBeat(t: Double, r: Double, mv: Double): Double =
        gauss(t, r - 0.16, 0.022, 0.10 * mv) + gauss(t, r, 0.011, mv) +
            gauss(t, r + 0.028, 0.009, -0.20 * mv) + gauss(t, r + 0.28, 0.038, 0.2 * mv)

    private fun heart(t: Double, mv: Double) = rs.sumOf { sinusBeat(t, it, mv) }

    private fun mainsHum(t: Double) = 0.9 * sin(2 * PI * 50.25 * t) + 0.25 * sin(2 * PI * 100.5 * t)

    private class Session(val processor: EcgSignalProcessor, val beats: List<SessionBeat>) {
        val peaks get() = beats.map { it.peakSampleIndex }
    }

    /** Chờ ổn định 3 giây rồi ghi [seconds] giây, như phiên đo thật */
    private fun record(seconds: Double, signal: (Double) -> Double): Session {
        val processor = EcgSignalProcessor()
        val beats = mutableListOf<SessionBeat>()
        processor.onBeatSegmentedWithIndex = { samples, peak -> beats.add(SessionBeat(samples, peak)) }
        for (i in 0 until ((seconds + 3) * fs).toInt()) {
            if (i == (3 * fs).toInt()) {
                beats.clear()
                processor.startSessionWaveformRecording()
            }
            processor.processSample(signal(i / fs).toFloat())
        }
        return Session(processor, beats)
    }

    private fun correlation(a: FloatArray, b: FloatArray): Double {
        val ma = a.average()
        val mb = b.average()
        var ab = 0.0
        var aa = 0.0
        var bb = 0.0
        for (i in a.indices) {
            ab += (a[i] - ma) * (b[i] - mb)
            aa += (a[i] - ma) * (a[i] - ma)
            bb += (b[i] - mb) * (b[i] - mb)
        }
        return ab / sqrt(aa * bb)
    }

    @Test
    fun mainsHumIsNotMistakenForMuscleTremor() {
        val s = record(30.0) { t -> heart(t, 0.5) + mainsHum(t) }
        val noise = s.processor.excludeNoisyStretches(s.peaks)
        assertTrue("Chỉ còn ${noise.cleanSeconds} giây sạch, run cơ ${noise.tremorSeconds} giây", noise.cleanSeconds > 28f)
    }

    @Test
    fun settlingDoesNotWaitForMainsHumToStop() {
        val processor = EcgSignalProcessor()
        for (i in 0 until (6 * fs).toInt()) processor.processSample((heart(i / fs, 0.5) + mainsHum(i / fs)).toFloat())
        assertEquals(SignalProblem.NONE, processor.settlingSignalCheck()?.problem)
    }

    @Test
    fun slowDriftIsRemovedFromTheRecordedWaveform() {
        // Đường nền lên xuống theo nhịp thở, 0,25 Hz: qua bộ lọc 0,5 Hz vẫn còn
        val s = record(30.0) { t -> heart(t, 0.6) + 0.8 * sin(2 * PI * 0.25 * t) }
        val wave = s.processor.getSessionWaveformDownsampled(step = 1)
        // Giữa hai nhịp (nửa giây sau đỉnh R) phải là đường nền
        val between = s.peaks.map { it + 180 }.filter { it in 360 until wave.size - 360 }.map { abs(wave[it]) }
        assertTrue("Nền giữa các nhịp còn lệch ${between.max()} mV", between.max() < 0.05f)
    }

    @Test
    fun cleaningKeepsPeaksInPlace() {
        val s = record(30.0) { t -> heart(t, 0.6) + mainsHum(t) }
        val wave = s.processor.getSessionWaveformDownsampled(step = 1)
        for (peak in s.peaks.filter { it in 100 until wave.size - 120 }) {
            val top = (peak - 20..peak + 20).maxBy { wave[it] }
            assertTrue("Đỉnh lệch ${top - peak} mẫu", abs(top - peak) <= 3)
            assertTrue("Đỉnh R còn ${wave[top]} mV", wave[top] in 0.38f..0.62f)
        }
    }

    @Test
    fun smallHeartbeatIsStillClearlyVisibleOnScreen() {
        // QRS 0,2 mV trên thang cố định 1,2 mV chỉ cao 1/6 đồ thị nên trông như đường phẳng
        val s = record(10.0) { t -> heart(t, 0.2) }
        val points = s.processor.getDisplayPoints()
        assertTrue("Sóng chỉ cao ${points.max() - points.min()} màn hình", points.max() - points.min() > 0.4f)
    }

    @Test
    fun driftDoesNotPushTheTraceToTheEdgeOfTheScreen() {
        val s = record(10.0) { t -> heart(t, 0.5) + 6.0 * sin(2 * PI * 0.2 * t) }
        val points = s.processor.getDisplayPoints()
        val atEdge = points.count { it <= 0.07f || it >= 0.93f } / points.size.toFloat()
        assertTrue("${(atEdge * 100).toInt()}% đồ thị nằm ở mép", atEdge < 0.05f)
    }

    @Test
    fun faintNoiseWithoutHeartbeatIsNotBlownUpOnScreen() {
        val random = java.util.Random(1)
        val s = record(10.0) { 0.01 * random.nextGaussian() }
        val points = s.processor.getDisplayPoints()
        assertTrue("Nhiễu nền bị phóng to ${points.max() - points.min()}", points.max() - points.min() < 0.2f)
    }

    @Test
    fun beatsAreRecutFromTheCleanWaveform() {
        val quiet = record(30.0) { t -> heart(t, 0.5) }
        val noisy = record(30.0) { t -> heart(t, 0.5) + mainsHum(t) }
        val reference = quiet.processor.recutOnCleanWaveform(quiet.beats)[10].samples
        val before = noisy.beats.drop(2).dropLast(2)
        val after = noisy.processor.recutOnCleanWaveform(before)
        assertEquals("Vị trí nhịp không đổi", before.map { it.peakSampleIndex }, after.map { it.peakSampleIndex })
        assertTrue(after.all { beat -> beat.samples.size == 200 && beat.samples.all { it in 0f..1f } })
        val worstBefore = before.minOf { correlation(it.samples, reference) }
        val worstAfter = after.minOf { correlation(it.samples, reference) }
        assertTrue("Độ giống nhịp sạch: $worstBefore -> $worstAfter", worstAfter > 0.97 && worstAfter > worstBefore)
    }

    @Test
    fun beatsAtTheEdgeOfTheSessionKeepTheirLiveSamples() {
        val s = record(5.0) { t -> heart(t, 0.5) }
        val edge = SessionBeat(FloatArray(200) { 0.5f }, 40)
        assertTrue(s.processor.recutOnCleanWaveform(listOf(edge)).single() === edge)
    }

    @Test
    fun quietBeatsBarelyChange() {
        val s = record(30.0) { t -> heart(t, 0.6) }
        val before = s.beats.drop(2).dropLast(2)
        val after = s.processor.recutOnCleanWaveform(before)
        val worst = before.indices.minOf { correlation(before[it].samples, after[it].samples) }
        assertTrue("Nhịp sạch bị đổi dạng: $worst", worst > 0.97)
    }

    /** Ngón tay cử động nhẹ: nhiễu 4-9 Hz, quá chậm để là run cơ và quá nhanh để là trôi nền */
    private fun fingerMovement(from: Double, to: Double): (Double) -> Double {
        val random = java.util.Random(2)
        val tones = List(30) { (4.0 + 5.0 * random.nextDouble()) to 2 * PI * random.nextDouble() }
        return { t -> if (t < from || t >= to) 0.0 else 0.12 / sqrt(15.0) * tones.sumOf { (f, p) -> sin(2 * PI * f * t + p) } }
    }

    @Test
    fun movementBetweenBeatsIsNotCleanSignal() {
        // Trên DS1 ghép nhiễu đồng hồ, loại nhiễu này làm nhịp thường bị báo thành nhịp thất dù lọt qua cả hai ngưỡng kia
        val shaky = fingerMovement(from = 13.0, to = 23.0)
        val s = record(30.0) { t -> heart(t, 0.5) + shaky(t) }
        val noise = s.processor.excludeNoisyStretches(s.peaks)
        assertTrue("Còn ${noise.cleanSeconds} giây sạch", noise.cleanSeconds in 16f..23f)
        assertTrue("Đoạn yên phải giữ", s.peaks.filter { it < 8 * 360 || it > 23 * 360 }.none { noise.isNoisyAt(it) })
    }

    @Test
    fun highElectrodeOffsetDoesNotFlattenTheWaveform() {
        // Điện áp nền da - điện cực đo được trên đồng hồ thật: 165 tới 287 mV
        val reference = record(10.0) { t -> heart(t, 0.5) }.processor.getSessionWaveformDownsampled(step = 1)
        val s = record(10.0) { t -> heart(t, 0.5) + 280.0 }
        val wave = s.processor.getSessionWaveformDownsampled(step = 1)
        assertTrue("Sóng bị phẳng, chỉ cao ${wave.max() - wave.min()} mV", wave.max() - wave.min() > 0.4f)
        assertTrue(correlation(wave, reference) > 0.99)
        assertEquals(false, s.processor.isFlatlineDetected())
    }

    @Test
    fun steadyElectrodeDriftDoesNotCutOffTheRPeaks() {
        // Trên đồng hồ thật điện áp nền trôi đều 3-4 mV mỗi giây. Bộ trừ nền từng bám nhanh ngay khi lệch 2 mV nên nuốt mất
        // đỉnh R, chỉ còn cú lõm phía sau, và nhịp bình thường bị gọi là nhịp thất
        val reference = record(20.0) { t -> heart(t, 0.6) }.processor.getSessionWaveformDownsampled(step = 1)
        val wave = record(20.0) { t -> heart(t, 0.6) + 200.0 + 4.0 * t }.processor.getSessionWaveformDownsampled(step = 1)
        assertTrue("Đỉnh R còn ${wave.max()} mV, đúng ra ${reference.max()}", wave.max() > 0.9f * reference.max())
        assertTrue("Đáy sóng ${wave.min()} mV, đúng ra ${reference.min()}", wave.min() > reference.min() - 0.1f)
        assertTrue("Độ giống ${correlation(wave, reference)}", correlation(wave, reference) > 0.98)
    }
}
